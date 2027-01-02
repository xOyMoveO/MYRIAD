package com.myriad.client.gui;

import static com.myriad.client.gui.polish.PolishDraw.*;
import static com.myriad.client.state.ClientPreferences.Option.*;
import static com.myriad.client.state.SettingsCatalog.Group.*;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.hud.SkillTextFormatter;
import com.myriad.MyriadClient;
import com.myriad.character.CharacterType;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.audio.SettingsAudio;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.lobby.LobbyNotices;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.gui.lobby.ProfileScreen;
import com.myriad.client.gui.lobby.QueueStrip;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.gui.polish.PolishDraw;
import com.myriad.client.gui.polish.PolishMotion;
import com.myriad.client.gui.polish.PolishSearch;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.input.TacticalMapInput;
import com.myriad.client.input.TacticalMapKeys;
import com.myriad.client.intro.TrialClient;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.client.render.MapPalette;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.SettingsCatalog;
import com.myriad.client.state.SettingsCatalog.Group;
import com.myriad.client.state.SettingsCatalog.Row;
import com.myriad.client.state.SettingsDraft;
import com.myriad.client.state.SettingsDraft.Preset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Instance settings, with one draft across category, search, map and profile visits. */
public final class ClientOptionsScreen extends PanelScreen {
    private enum Dialog { RESET, RESET_ALL, LEAVE, PRESET, EFFECT, HERO, ERROR }
    private record Resume(String query, int first, Row row, Group group, CharacterType hero) {}
    private final Screen parent;
    private final ClientPreferences prefs;
    private final SettingsDraft draft;
    private final Object world = minecraft.level, connection = minecraft.getConnection();
    private final UUID profile = minecraft.getUser().getProfileId();
    private final Map<Row, PolishButton> titles = new LinkedHashMap<>();
    private final Map<Row, AbstractWidget> values = new LinkedHashMap<>();
    private final Map<String, String> sections = new LinkedHashMap<>();
    private final List<Row> all = SettingsCatalog.all();
    private List<Row> rows = List.of();
    private Group group = HOME;
    private Row selected, jump;
    private CharacterType activeHero, hero;
    private Preset proposal;
    private Dialog dialog;
    private Resume resume, beforeSearch;
    private QueueStrip queue;
    private PolishSearch search;
    private PolishButton apply, cancel, clear, muteButton, listenButton, defaultButton, revertButton;
    private boolean focusSearch;
    private int lastMouseX = -1, lastMouseY = -1;
    private String query = "", status = "";
    private int left, top, total, content, middle, body, foot, preview, rowHeight, count, first, max;
    private int dx, dy, dw, dh, detailScroll, detailLimit;
    private boolean refreshing, queued, focusJump;
    private long transition, opened, messageTime;

    public ClientOptionsScreen(Screen parent) {
        this(parent, ClientPreferences.get());
    }

    ClientOptionsScreen(Screen parent, ClientPreferences preferences) {
        super(text("title"), null);
        this.parent = parent;
        prefs = preferences;
        draft = new SettingsDraft(prefs);
        hero = activeHero = currentHero();
        opened = MenuMotion.nowMs();
    }

    static Component text(String key, Object... args) { return Component.translatable("myriad.options." + key, args); }
    private static Component t(String key, Object... args) { return Component.translatable("myriad.settings461." + key, args); }
    private static Component ux(String key) { return Component.translatable("myriad.settingsUx." + key); }
    private static Component name(Group group) { return t(group == CONTROL ? "controls" : group.name().toLowerCase(Locale.ROOT)); }
    private static Component heroName(CharacterType role) { return role == null ? t("choose") : Component.translatable(role.nameKey()); }
    private static Component presetName(Preset preset) { return t(preset == null ? "custom" : preset.name().toLowerCase(Locale.ROOT)); }
    private static Component label(Row row) {
        var base = Component.translatable(row.label(), "");
        if (row.label().startsWith("myriad.options.") || row.label().startsWith("myriad.map_options.")) {
            String value = base.getString().strip();
            if (value.endsWith("%")) value = value.substring(0, value.length() - 1).strip();
            if (value.endsWith(":") || value.endsWith("·")) value = value.substring(0, value.length() - 1).strip();
            return Component.literal(value);
        }
        return base;
    }

    private Component groupLabel(Group category, int room) {
        var full = name(category);
        return font.width(full) <= room ? full : ux("category." + category.name().toLowerCase(Locale.ROOT));
    }

    private Component rowLabel(Row row, int room) {
        var full = label(row);
        // Action names live in the right-hand control. The left column identifies what the action affects.
        return switch (row.id()) {
            case "skill_keys", "editor", "map_options", "blocked", "tactical_map" -> ux("label." + row.id());
            default -> font.width(full) > room && (row.id().equals("hero") || row.id().equals("preset"))
                    ? ux("label." + row.id()) : full;
        };
    }

    private CharacterType currentHero() {
        var data = ClientDataHolder.currentPlayerSnapshot(minecraft);
        return data == null ? null : CharacterType.byId(data.characterId());
    }
    private boolean valid() {
        return world == minecraft.level && connection == minecraft.getConnection()
                && profile.equals(minecraft.getUser().getProfileId());
    }
    public boolean modal() { return dialog != null; }
    public boolean reduceEffects() { return !draft.on(ANIMATIONS) || draft.on(FLASH_LIMIT) || !draft.on(UI_QUALITY) || draft.on(UI_MODE); }
    public int descriptionScale() { return draft.value(TEXT_SCALE); }
    public boolean contrast() { return draft.on(HIGH_CONTRAST); }

    /** A key-editor shortcut and a deterministic entry point for client acceptance. */
    public void openOption(Option key) {
        Row target = SettingsCatalog.get(key.name());
        if (target == null || !valid()) return;
        route(target);
        if (minecraft.gui.screen() == this) rebuildWidgets();
        else minecraft.gui.setScreen(this);
    }

    private boolean searching() { return !query.isBlank(); }
    private boolean available(Row row) {
        return switch (row.id()) {
            case "intro" -> minecraft.level == null && TrialClient.enabled();
            case "tactical_map" -> TacticalMapInput.enabled();
            default -> true;
        };
    }

    private void home(String id, String section) {
        var row = SettingsCatalog.get(id);
        if (row != null && available(row)) sections.putIfAbsent(id, section);
    }
    private List<Row> list() {
        sections.clear();
        if (searching()) return SettingsCatalog.search(query).stream().filter(this::available).toList();
        if (group == HOME) {
            home("preset", "quick");
            home("hero", "quick");
            for (String pin : draft.pins()) home(pin, "pinned");
            for (String id : prefs.recent()) home(id, "recent");
            for (String id : List.of("skill_keys", "editor", "CAMERA", "UI_VOLUME", "map_options", "intro")) home(id, "quick");
            return sections.keySet().stream().map(SettingsCatalog::get).toList();
        }
        return all.stream().filter(r -> r.group() == group && available(r) && (r.hero().isEmpty()
                || hero != null && r.hero().equals(hero.getId()))).toList();
    }
    private void route(Row target) {
        if (searching()) resume = new Resume(query, first, target, group, hero);
        group = target.group();
        if (!target.hero().isEmpty()) hero = CharacterType.byId(target.hero());
        query = "";
        jump = target;
        focusJump = true;
        selected = target;
        first = detailScroll = 0;
        transition = MenuMotion.nowMs();
        SettingsAudio.stop();
    }
    private void navigate(Group next) {
        group = next;
        beforeSearch = resume = null;
        query = "";
        selected = jump = null;
        first = detailScroll = 0;
        transition = MenuMotion.nowMs();
        SettingsAudio.stop();
        rebuildWidgets();
        if (next == HEROES && hero == null) show(Dialog.HERO);
    }
    private void refreshSearch(String value) {
        if (query.isEmpty() && !value.isEmpty()) beforeSearch = new Resume("", first, selected, group, hero);
        query = value;
        refreshing = true;
        first = detailScroll = 0;
        selected = jump = null;
        resume = null;
        if (value.isEmpty() && beforeSearch != null) {
            first = beforeSearch.first();
            selected = beforeSearch.row();
            group = beforeSearch.group();
            hero = beforeSearch.hero();
            beforeSearch = null;
        }
        SettingsAudio.stop();
    }

    private void clearSearch() {
        focusSearch = true;
        focusJump = false;
        refreshSearch("");
        rebuildWidgets();
    }

    private void focusResult() {
        if (selected == null) return;
        var target = !searching() && selected.option() != null ? values.get(selected) : titles.get(selected);
        if (target != null && target.active && target.visible) setFocused(target);
    }

    private void select(Row row) {
        if (row == selected) return;
        if (SettingsAudio.playing() != row.option()) SettingsAudio.stop();
        selected = row;
        detailScroll = 0;
        transition = MenuMotion.nowMs();
        titles.forEach((r,b) -> b.selected(r == row));
        syncPreview();
    }
    private void activate(Row row) {
        select(row);
        if (searching()) {
            route(row);
            rebuildWidgets();
        } else if (row.option() == null && row.element() == null) {
            switch (row.id()) {
                case "hero" -> show(Dialog.HERO);
                case "editor" -> minecraft.gui.setScreen(new HudEditorScreen(this));
                case "skill_keys" -> minecraft.gui.setScreen(new SkillKeyScreen(this, null));
                case "intro" -> TrialClient.open(this);
                case "map_options" -> minecraft.gui.setScreen(new MapOptionsScreen(this, draft, 1));
                case "blocked" -> {
                    if (online()) minecraft.gui.setScreen(new ProfileScreen(this, 4));
                    else message("offline");
                }
                case "tactical_map" -> {
                    if (TacticalMapKeys.legacy() || TacticalMapKeys.warning(minecraft.options) != null)
                        TacticalMapKeys.prompt(this);
                    else minecraft.gui.setScreen(new SkillKeyScreen(this, null));
                }
                case "preset" -> navigate(GRAPHICS);
            }
        } else if (preview == 0) show(Dialog.EFFECT);
        else rebuildWidgets();
    }
    private boolean online() {
        var lobby = LobbyClient.snapshot();
        return minecraft.player != null && lobby != null && !lobby.participant();
    }

    private Component value(Row row) {
        if (row.option() != null) return format(row.option(), draft.value(row.option()));
        if (row.element() != null) return toggle(draft.visible(row.element()));
        return switch (row.id()) {
            case "hero" -> heroName(hero);
            case "preset" -> presetName(draft.preset());
            case "tactical_map" -> MyriadClient.KEY_TACTICAL_MAP.getTranslatedKeyMessage();
            default -> ux("action." + row.id());
        };
    }
    private static Component toggle(boolean active) { return Component.translatable(active ? "options.on" : "options.off"); }
    private static Component format(Option key, int v) {
        if (key == HERO_SKIN) return Component.translatable(v == 1 ? "myriad.skin.hero" : "myriad.skin.profile");
        if (key.max == 1) return toggle(v == 1);
        return switch (key) {
            case PARTY_PRIVACY -> Component.translatable("myriad.party." + List.of("all", "favorites", "deny").get(v));
            case PARTY_COOLDOWN, NOTICE_SECONDS -> t("seconds", v);
            case UI_QUALITY, UI_ACCENT, UI_MODE, UI_INTRO, VOICE_LANGUAGE -> Astral.text(key.name().toLowerCase(Locale.ROOT) + "." + v);
            case MAP_AI -> Component.translatable("myriad.map_options.ai" + v);
            case REALM_ROLL -> Component.translatable("myriad.inversion.mode." + v);
            case MAP_PALETTE -> Component.translatable("myriad.map_options.palette" + v);
            case MAP_ALLY, MAP_ENEMY -> Component.literal(String.format(Locale.ROOT, "#%06X", v));
            default -> key.max == 3 ? text("quality" + v) : Component.literal(v + "%");
        };
    }

    private boolean changed(Row row) {
        if (row.option() != null) return draft.changed(row.option());
        if (row.element() != null) return draft.changed(row.element());
        return row.id().equals("map_options") && !draft.filters().equals(prefs.filters());
    }
    private void edit(Row row, int value) {
        select(row);
        if (row.option() != null) draft.set(row.option(), value);
        else draft.visible(row.element(), value == 1);
        if (row.option() != null && SettingsAudio.playing() == row.option()) SettingsAudio.tick(draft);
        syncPreview();
        syncActions();
        if (row.option() == PARTY_PRIVACY || row.option() == UI_MODE || row.option() == MAP_PALETTE
                || row.option() == UI_QUALITY || row.option() == ANIMATIONS || row.option() == FLASH_LIMIT) rebuildWidgets();
    }
    private void apply(boolean exit) {
        if (!valid()) { minecraft.gui.setScreen(null); return; }
        SettingsAudio.stop();
        int oldPrivacy = PARTY_PRIVACY.value();
        if (prefs.protectedFile()) { show(Dialog.ERROR); return; }
        if (!draft.dirty() && !prefs.canRetrySave()) return;
        if (!draft.apply()) {
            PanelAudio.play(PanelAudio.Cue.ERROR);
            show(Dialog.ERROR);
            return;
        }
        if (PARTY_PRIVACY.value() != oldPrivacy) LobbyNotices.reviewPrivacy();
        PanelAudio.play(PanelAudio.Cue.SAVE);
        if (exit) minecraft.gui.setScreen(parent);
        else {
            message("saved");
            dialog = null;
            rebuildWidgets();
        }
    }
    private void defaults(boolean everything) {
        if (everything || group == HOME) draft.clearPins();
        for (Row row : all) {
            if (!everything && (row.group() != group || !row.hero().isEmpty()
                    && (hero == null || !row.hero().equals(hero.getId())))) continue;
            if (row.option() != null) draft.set(row.option(), row.option().initial);
            if (row.element() != null) draft.visible(row.element(), HudLayoutConfig.defaults(row.element()).visible());
        }
        closeDialog();
    }
    private void show(Dialog next) {
        SettingsAudio.stop();
        opened = MenuMotion.nowMs();
        dialog = next;
        detailScroll = 0;
        rebuildWidgets();
    }
    private void closeDialog() {
        SettingsAudio.stop();
        dialog = null;
        detailScroll = 0;
        focusJump = true;
        rebuildWidgets();
    }
    private void message(String key) { status = key; messageTime = MenuMotion.nowMs(); }
    private void requestExit() {
        if (draft.dirty()) show(Dialog.LEAVE);
        else minecraft.gui.setScreen(parent);
    }

    @Override public void onClose() {
        if (dialog != null) { closeDialog(); return; }
        if (resume != null) {
            query = resume.query();
            first = resume.first();
            group = resume.group();
            selected = resume.row();
            hero = resume.hero();
            resume = null;
            focusJump = true;
            rebuildWidgets();
        } else if (!query.isEmpty()) clearSearch();
        else requestExit();
    }
    @Override public void removed() {
        SettingsAudio.stop();
        super.removed();
    }
    @Override public void tick() {
        if (!valid()) { minecraft.gui.setScreen(null); return; }
        SettingsAudio.tick(draft);
        var now = currentHero();
        if (now != activeHero && dialog == null) {
            activeHero = hero = now;
            if (group == HEROES || group == HOME) { first = 0; selected = null; refreshing = true; }
        }
        if (queue != null && dialog == null) {
            queue.refresh();
            if (queued != queue.visible) refreshing = true;
        }
        if (refreshing) rebuildWidgets();
        syncPreview();
        syncActions();
    }

    @Override protected void buildPanel() {
        boolean reuseSearch = refreshing && search != null && search.getValue().equals(query);
        refreshing = false;
        apply = cancel = clear = muteButton = listenButton = defaultButton = revertButton = null;
        titles.clear();
        values.clear();
        total = Math.min(width - 12, Math.min(960, height * 2));
        left = (width - total) / 2;
        top = Math.clamp(height / 9, 31, 56);
        foot = height - Math.clamp(height / 12, 27, 40);
        int side = Math.clamp(total / 5, 80, 160);
        content = left + side + 5;
        preview = total >= 515 && height >= 258 ? Math.clamp(total * 30 / 100, 156, 272) : 0;
        middle = left + total - content - (preview == 0 ? 0 : preview + 5);
        body = top + 31;
        rowHeight = Math.clamp((foot - body - 8) / 7, 24, 44);
        count = Math.max(1, (foot - body - 8) / rowHeight);
        rows = list();
        max = Math.max(0, rows.size() - count);
        if (jump != null) {
            first = Math.max(0, rows.indexOf(jump) - 1);
            jump = null;
        }
        first = Math.clamp(first, 0, max);
        if (selected == null || rows.indexOf(selected) < first || rows.indexOf(selected) >= first + count)
            selected = rows.isEmpty() ? null : rows.get(first);
        if (dialog != null) { modalControls(); return; }
        int headY = (top - 20) / 2;
        int right = left + total;
        int sw = Math.clamp(total / 3, 92, 216);
        int clearWidth = Math.max(36, font.width(ux("clear")) + 12);
        int searchX = right - sw - clearWidth - 28;
        // Reuse native caret, selection and IME state while filtering. Never replace the field mid-keystroke.
        if (!reuseSearch || search.getWidth() != sw || search.getX() != searchX || search.getY() != headY)
            search = ui.search(searchX, headY, sw, 20, t("search"), query, this::refreshSearch);
        place("query", search);
        if (draft.on(KEY_HINTS)) search.setTooltip(Tooltip.create(ux("searchHint")));
        clear = place("clear", ui.button(right - 24 - clearWidth, headY, clearWidth, 20, ux("clear"),
                Kind.SECONDARY, this::clearSearch).material(Face.COMPACT));
        clear.active = !query.isEmpty();
        clear.setTooltip(Tooltip.create(t("clear")));
        if (resume == null) place("back", ui.icon(right - 20, headY, 20, ux("close"), "close", this::requestExit));
        else place("back", ui.icon(right - 20, headY, 20, ux("results"), "back", this::onClose));
        queue = place("queue", new QueueStrip(search.getX() - 4, headY, Math.clamp(total / 3, 75, 160), 20));
        queued = queue.visible;
        int space = foot - top - 18;
        for (var g : Group.values()) {
            int y = top + 7 + space * g.ordinal() / 9;
            int bottom = top + 7 + space * (g.ordinal() + 1) / 9;
            var tab = place("group." + g, ui.button(left + 5, y, side - 10, bottom - y,
                    groupLabel(g, side - 30), Kind.ROW, () -> navigate(g)).selected(!searching() && g == group));
            if (!tab.getMessage().equals(name(g))) tab.setTooltip(Tooltip.create(name(g)));
        }
        int headerX = content + middle - 6;
        if (max > 0) {
            scrollButton(headerX - 40, -1);
            scrollButton(headerX - 19, 1);
            headerX -= 43;
        }
        if (preview == 0) {
            int bw = Math.min(68, middle / 3);
            place("effect", ui.button(headerX - bw, top + 6, bw, 19, t("expand"), Kind.SECONDARY,
                    () -> show(Dialog.EFFECT))).active = selected != null;
        } else if (selected != null) previewControls(left + total - preview, top, preview, foot - top - 5);
        for (int i = first; i < Math.min(rows.size(), first + count); i++)
            buildRow(rows.get(i), body + (i - first) * rowHeight);
        footer();
        primary("group." + group);
    }

    @Override protected void setInitialFocus() {
        if (focusSearch && dialog == null) {
            focusSearch = false;
            setFocused(search);
        } else if (focusJump && dialog == null && titles.containsKey(selected)) {
            focusJump = false;
            focusResult();
        } else super.setInitialFocus();
    }
    private void scrollButton(int x, int direction) {
        var button = place("scroll" + direction, ui.button(x, top + 6, 19, 19,
                Component.literal(direction > 0 ? "›" : "‹"), Kind.SECONDARY, () -> scroll(direction * count)));
        button.setTooltip(Tooltip.create(t(direction > 0 ? "next" : "previous")));
        button.active = direction > 0 ? first < max : first > 0;
    }
    private Component caption(Row row) {
        if (searching()) return name(row.group());
        if (group != HOME) return null;
        String section = sections.get(row.id());
        if ("quick".equals(section)) return null;
        int index = rows.indexOf(row);
        if (index > first && section.equals(sections.get(rows.get(index - 1).id()))) return null;
        return t(section);
    }

    private void buildRow(Row row, int y) {
        int x = content + 6;
        int w = middle - 12;
        int h = rowHeight - 2;
        boolean pin = !row.id().equals("preset") && !row.id().equals("hero");
        boolean audio = row.option() != null && SettingsAudio.CHANNELS.contains(row.option());
        int side = pin ? 19 : 0;
        if (pin) {
            boolean pinned = draft.pinned(row.id());
            var star = place("pin." + row.id(), ui.button(x + w - 18, y + (h - 18) / 2, 18, 18,
                    Component.literal(pinned ? "★" : "☆"), Kind.TAB, () -> {
                        draft.pin(row.id());
                        rebuildWidgets();
                    }).selected(pinned));
            star.setTooltip(Tooltip.create(t(pinned ? "unfavorite" : "favorite")));
        }
        if (audio && !searching()) {
            side += 19;
            place("play." + row.id(), ui.icon(x + w - side, y + (h - 18) / 2, 18, t("listen"), "music",
                    () -> listen(row)));
        }
        boolean link = row.option() == null && row.element() == null && !row.id().equals("preset");
        int widgetW = Math.min(188, Math.max(69, (w - side) * 48 / 100));
        if (link) widgetW = Math.clamp(widgetW, 72, 123);
        int titleW = w - widgetW - side;
        int widgetX = x + titleW;
        int offset = caption(row) == null ? 0 : 10;
        var shown = rowLabel(row, titleW - 20);
        var title = place("name." + row.id(), ui.button(x, y + offset, titleW, h - offset, shown, Kind.ROW,
                () -> activate(row)).selected(row == selected));
        titles.put(row, title);
        if (preview == 0 || font.width(shown) > titleW - 20)
            title.setTooltip(Tooltip.create(label(row).copy().append("\n").append(Component.translatable(row.hint()))));
        var key = row.option();
        AbstractWidget control;
        if (searching()) {
            control = ui.button(widgetX, y, widgetW, h, link ? ux("locate") : value(row), Kind.TAB, () -> activate(row));
        } else if (row.id().equals("preset")) {
            var preset = draft.preset();
            var options = new java.util.ArrayList<>(java.util.Arrays.stream(Preset.values()).map(ClientOptionsScreen::presetName).toList());
            if (preset == null) options.add(t("custom"));
            control = ui.dropdown(widgetX, y + 1, widgetW, h - 2, options, preset == null ? 4 : preset.ordinal(), i -> {
                if (i < Preset.values().length) { proposal = Preset.values()[i]; show(Dialog.PRESET); }
            });
        } else if (row.element() != null || key != null && key != HERO_SKIN && key.max == 1) {
            boolean on = row.element() != null ? draft.visible(row.element()) : draft.on(key);
            var toggle = ui.toggle(widgetX, y, widgetW, h, toggle(on), on, v -> {
                var current = values.get(row);
                if (current != null) current.setMessage(toggle(v));
                edit(row, v ? 1 : 0);
            });
            control = toggle;
        } else if (key == MAP_ALLY || key == MAP_ENEMY) {
            control = ui.button(widgetX, y + 1, widgetW, h - 2, value(row), Kind.SECONDARY,
                    () -> minecraft.gui.setScreen(new MapOptionsScreen(this, draft, 1)));
        } else if (key == null) {
            int actionH = Math.min(24, h - 2);
            var action = ui.button(widgetX, y + (h - actionH) / 2, widgetW, actionH, value(row), Kind.SECONDARY,
                    () -> activate(row)).material(Face.COMPACT);
            if (row.id().equals("blocked") && !online()) {
                action.active = false;
                action.setTooltip(Tooltip.create(t("offline")));
            }
            control = action;
        } else if (key.max <= 4) {
            control = ui.dropdown(widgetX, y + 1, widgetW, h - 2,
                    IntStream.rangeClosed(0, key.max).mapToObj(v -> format(key, v)).toList(),
                    draft.value(key), v -> edit(row, v));
        } else {
            control = ui.slider(widgetX, y, widgetW, h, label(row), key.min, key.max, 1, draft.value(key),
                    v -> format(key, v), v -> edit(row, v));
        }
        values.put(row, place("value." + row.id(), control));
    }

    private void footer() {
        int x = left, y = foot + 1, h = Math.min(26, height - foot - 5);
        int step = Math.min(110, (total - 4) / 4);
        var reset = place("reset", ui.button(x, y, step - 3, h, group == HOME ? ux("clearPins") : t("resetPage"),
                Kind.SECONDARY, () -> show(Dialog.RESET)));
        reset.active = !searching() && (group != HEROES || hero != null) && (group != HOME || !draft.pins().isEmpty());
        if (group == HOME) reset.setTooltip(Tooltip.create(t("resetHome")));
        place("all", ui.button(x + step, y, step - 3, h, t("resetAll"), Kind.SECONDARY, () -> show(Dialog.RESET_ALL)));
        cancel = place("cancel", ui.button(x + total - 2 * step + 3, y, step - 3, h, t("undo"), Kind.SECONDARY,
                this::requestExit).material(Face.BACK));
        apply = place("apply", ui.button(x + total - step + 3, y, step - 3, h, t("apply"), Kind.PRIMARY,
                () -> apply(false)));
        syncActions();
    }

    private void syncActions() {
        if (apply == null) return;
        boolean dirty = draft.dirty();
        if (dirty && status.equals("saved")) status = "";
        boolean justSaved = status.equals("saved") && MenuMotion.nowMs() - messageTime < 3000;
        apply.active = !prefs.protectedFile() && (dirty || prefs.canRetrySave());
        Component next = prefs.protectedFile() ? ux("readOnly") : prefs.canRetrySave() ? t("retry")
                : dirty ? ux("applyDraft") : justSaved ? t("saved") : t("apply");
        if (!apply.getMessage().equals(next)) apply.setMessage(next);
        if (prefs.protectedFile()) apply.setTooltip(Tooltip.create(t("readonly")));
        Component exit = dirty ? t("undo") : t("close");
        if (!cancel.getMessage().equals(exit)) cancel.setMessage(exit);
    }

    private void listen(Row row) {
        select(row);
        if (SettingsAudio.playing() == row.option()) SettingsAudio.stop();
        else if (!SettingsAudio.play(row.option(), draft, hero == null ? "tianxing" : hero.getId()))
            message(SettingsAudio.audible(row.option(), draft) ? "missing" : "muted");
        rebuildWidgets();
    }
    private void previewControls(int x, int y, int w, int h) {
        int half = (w - 20) / 2, bottom = y + h - 27;
        listenButton = place("listen", ui.button(x + 8, bottom - 23, w - 16, 20, t("listen"), Kind.PRIMARY,
                () -> listen(selected)));
        muteButton = place("mute", ui.button(x + 8, bottom, half, 19, t("mute"), Kind.SECONDARY, () -> {
            draft.mute(selected.option());
            SettingsAudio.stop();
            rebuildWidgets();
        }));
        defaultButton = place("default", ui.button(x + w - half - 8, bottom, half, 19, t("resetOne"), Kind.SECONDARY,
                () -> restore(true)));
        revertButton = place("revert", ui.button(x + 8, bottom, half, 19, ux("revert"), Kind.SECONDARY,
                () -> restore(false)).material(Face.COMPACT));
        revertButton.setTooltip(Tooltip.create(ux("revertHint")));
        syncPreview();
    }

    private void restore(boolean defaults) {
        var key = selected.option();
        if (key != null) draft.set(key, defaults ? key.initial : prefs.value(key));
        else {
            var element = selected.element();
            draft.visible(element, (defaults ? HudLayoutConfig.defaults(element) : prefs.state(element)).visible());
        }
        SettingsAudio.stop();
        rebuildWidgets();
    }

    private void syncPreview() {
        if (defaultButton == null || selected == null) return;
        var key = selected.option();
        boolean audio = key != null && SettingsAudio.CHANNELS.contains(key);
        boolean editable = !searching() && (key != null || selected.element() != null);
        defaultButton.visible = editable;
        defaultButton.active = editable && (key != null ? draft.value(key) != key.initial
                : draft.visible(selected.element()) != HudLayoutConfig.defaults(selected.element()).visible());
        muteButton.visible = muteButton.active = listenButton.visible = listenButton.active = audio && editable;
        boolean revert = editable && changed(selected);
        revertButton.visible = revertButton.active = revert;
        int bottom = defaultButton.getY(), x = muteButton.getX(), half = muteButton.getWidth();
        revertButton.setX(audio ? defaultButton.getX() : x);
        revertButton.setY(audio ? bottom - 23 : bottom);
        if (audio) {
            listenButton.setWidth(revert ? half : defaultButton.getX() + half - x);
            Component mute = t(draft.on(key) ? "mute" : "unmute");
            Component play = t(SettingsAudio.playing() == key ? "stop" : "listen");
            if (!muteButton.getMessage().equals(mute)) muteButton.setMessage(mute);
            if (!listenButton.getMessage().equals(play)) listenButton.setMessage(play);
        }
    }

    private void scroll(int delta) {
        int next = Math.clamp(first + delta, 0, max);
        if (next == first) return;
        first = next;
        SettingsAudio.stop();
        selected = null;
        detailScroll = 0;
        rebuildWidgets();
    }
    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        int dir = -(int) Math.signum(dy);
        if (dialog == Dialog.EFFECT || dialog == null && preview > 0 && x >= left + total - preview)
            detailScroll = Math.clamp(detailScroll + dir * 16, 0, detailLimit);
        else if (dialog == null) scroll(dir);
        return true;
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        boolean clearHit = clear != null && clear.active && clear.isMouseOver(event.x(), event.y())
                && event.button() == InputConstants.MOUSE_BUTTON_LEFT;
        boolean wasSearching = searching();
        boolean handled = super.mouseClicked(event, twice);
        if (clearHit && handled && query.isEmpty()) setFocused(search);
        else if (handled && wasSearching && resume != null && !searching()) focusResult();
        else if (handled && getFocused() != null && !children().contains(getFocused())) setInitialFocus();
        return handled;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (dialog == null && event.key() == InputConstants.KEY_F
                && (event.hasControlDownWithQuirk() || event.hasControlDown())) {
            setFocused(search);
            search.moveCursorTo(query.length(), false);
            search.setHighlightPos(0);
            return true;
        }
        if (dialog == null && search != null && search.isFocused()) {
            if (event.key() == InputConstants.KEY_ESCAPE && !query.isEmpty()) {
                clearSearch();
                return true;
            }
            if (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER
                    || event.key() == InputConstants.KEY_DOWN) {
                if (refreshing) rebuildWidgets();
                if (!rows.isEmpty()) {
                    if (event.key() == InputConstants.KEY_DOWN) setFocused(titles.get(rows.get(first)));
                    else if (searching()) activate(rows.get(first));
                }
                return true;
            }
            return super.keyPressed(event);
        }
        if (event.key() == InputConstants.KEY_PAGEUP || event.key() == InputConstants.KEY_PAGEDOWN) {
            int by = event.key() == InputConstants.KEY_PAGEUP ? -1 : 1;
            if (dialog == Dialog.EFFECT || event.hasShiftDown())
                detailScroll = Math.clamp(detailScroll + 32 * by, 0, detailLimit);
            else if (dialog == null) scroll(by * count);
            return true;
        }
        boolean handled = super.keyPressed(event);
        if (dialog == null && getFocused() != null && (event.key() == InputConstants.KEY_TAB
                || event.key() == InputConstants.KEY_UP || event.key() == InputConstants.KEY_DOWN)) {
            for (var row : titles.keySet()) {
                if (titles.get(row) == getFocused() || values.get(row) == getFocused()) {
                    select(row);
                    break;
                }
            }
        }
        return handled;
    }

    private void modalControls() {
        dw = Math.min(total, dialog == Dialog.HERO ? 540 : 390);
        dh = Math.min(height - 8, switch (dialog) {
            case HERO, EFFECT -> 300;
            case PRESET -> 108 + draft.difference(proposal).size() * 17;
            case LEAVE -> 74 + font.split(t("discardHint"), dw - 24).size() * (font.lineHeight + 2);
            default -> 126;
        });
        dx = (width - dw) / 2;
        dy = (height - dh) / 2;
        if (dialog == Dialog.EFFECT && selected != null) {
            previewControls(dx, dy, dw, dh);
            place("dismiss", ui.icon(dx + dw - 26, dy + 5, 19, t("close"), "close", this::closeDialog));
            primary("dismiss");
            return;
        }
        if (dialog == Dialog.HERO) {
            int columns = 5, cell = (dw - 16) / columns, step = (dh - 57) / 4;
            int i = 0;
            for (var entry : CharacterType.values()) {
                var choose = entry;
                int x = dx + 8 + i % columns * cell, y = dy + 25 + i / columns * step;
                var portrait = Identifier.parse("myriad:textures/gui/sprites/portraits/" + entry.getId() + ".png");
                place("hero." + entry.getId(), ui.card(x, y, cell - 2, step - 2, heroName(entry),
                        Component.empty(), portrait, () -> {
                            hero = choose;
                            dialog = null;
                            navigate(HEROES);
                        }).selected(entry == hero));
                i++;
            }
        }
        int n = dialog == Dialog.LEAVE ? 3 : dialog == Dialog.HERO || dialog == Dialog.ERROR ? 1 : 2;
        int span = (dw - 12) / n, y = dy + dh - 28;
        place("dismiss", ui.button(dx + 8, y, span - 4, 20,
                t(dialog == Dialog.LEAVE ? "stay" : dialog == Dialog.ERROR ? "close" : "undo"),
                Kind.SECONDARY, this::closeDialog));
        primary("dismiss");
        if (n == 1) return;
        if (dialog == Dialog.LEAVE) {
            place("discard", ui.button(dx + 8 + span, y, span - 4, 20, t("discard"), Kind.DANGER,
                    () -> minecraft.gui.setScreen(parent)));
            var leave = place("leave", ui.button(dx + 8 + 2 * span, y, span - 4, 20,
                    prefs.protectedFile() ? ux("readOnly") : t("leave"), Kind.PRIMARY, () -> apply(true)));
            leave.active = !prefs.protectedFile();
            if (!leave.active) leave.setTooltip(Tooltip.create(t("readonly")));
        } else if (dialog == Dialog.PRESET) {
            place("stage", ui.button(dx + 8 + span, y, span - 4, 20, t("stage"), Kind.PRIMARY, () -> {
                draft.preview(proposal);
                closeDialog();
            }));
        } else {
            place("confirm", ui.button(dx + 8 + span, y, span - 4, 20, t("confirm"), Kind.DANGER,
                    () -> defaults(dialog == Dialog.RESET_ALL)));
        }
    }

    private void drawDialog(GuiGraphicsExtractor g) {
        if (dialog == Dialog.EFFECT && selected != null) {
            panel(g, dx, dy, dw, dh);
            drawPreview(g, dx, dy, dw, dh);
            return;
        }
        var title = switch (dialog) {
            case LEAVE -> Component.translatable("myriad.ui.pending", draft.changeCount());
            case HERO -> t("choose");
            case RESET -> group == HOME ? ux("clearPins") : t("resetPage");
            case RESET_ALL -> t("resetAll");
            case PRESET -> t("diff", presetName(proposal));
            default -> text("unsaved");
        };
        PolishDraw.dialog(g, width, height, dx, dy, dw, dh, title, opened);
        if (dialog == Dialog.HERO) return;
        int y = dy + 30;
        Component hint = switch (dialog) {
            case RESET -> group == HEROES ? t("resetRole", heroName(hero))
                    : group == HOME ? t("resetHome") : t("scope", name(group));
            case RESET_ALL -> t("scopeAll");
            case LEAVE -> t("discardHint");
            case ERROR -> t(prefs.protectedFile() ? "readonly" : "failed");
            case PRESET -> draft.difference(proposal).isEmpty() ? t("same") : t("preset.hint");
            default -> Component.empty();
        };
        if (dialog == Dialog.PRESET) {
            for (var key : draft.difference(proposal)) {
                var row = SettingsCatalog.get(key.name());
                PolishDraw.text(g, t("compare", label(row), format(key, draft.value(key)), format(key, draft.proposed(proposal, key))),
                        dx + 12, y, dw - 24, JADE);
                y += Math.min(17, (dh - 92) / 6);
            }
        }
        wrapped(g, hint, dx + 12, y, dw - 24, dy + dh - y - 31, dialog == Dialog.ERROR ? DANGER : TEXT);
    }

    private Component restriction(Row row) {
        var key = row.option();
        if (row.id().equals("blocked") && !online()) return t("offline");
        if (key == null) return null;
        if (key == HURT_DIRECTION && !draft.on(HURT)) return t("restricted", label(SettingsCatalog.get("HURT")));
        if ((key == SIGNAL_VOLUME || key == SIGNAL_VOICE || key == SIGNAL_CAPTIONS) && !draft.on(TEAM_SIGNALS))
            return t("restricted", label(SettingsCatalog.get("TEAM_SIGNALS")));
        if ((key == SIGNAL_VOLUME || key == SIGNAL_VOICE) && !draft.on(SIGNAL_SOUND))
            return t("restricted", label(SettingsCatalog.get("SIGNAL_SOUND")));
        if (key == SULAN_CAMERA && !draft.on(CAMERA)) return t("restricted", label(SettingsCatalog.get("CAMERA")));
        if (reduceEffects() && (key == UI_PARTICLES || key == UI_BLUR || key == UI_SPEED || key == UI_BACKGROUND
                || key == SULAN_QUALITY || key == TIDE_QUALITY || key == TWIN_TRANSITION || key == SULAN_CAMERA)) return t("limited");
        return null;
    }

    private int previewLine(GuiGraphicsExtractor g, Component line, int x, int y, int w, int color) {
        float scale = descriptionScale() / 100f;
        var lines = SkillTextFormatter.wrapComponent(font, line, Math.max(1, (int) (w / scale)), color);
        g.pose().pushMatrix().translate(x, y).scale(scale, scale);
        int py = 0;
        for (var part : lines) {
            g.text(font, part, 0, py, color, false);
            py += font.lineHeight + 3;
        }
        g.pose().popMatrix();
        return y + Math.round(py * scale) + 4;
    }

    private int previewCallout(GuiGraphicsExtractor g, Component line, int x, int y, int w, int color, int bg) {
        float scale = descriptionScale() / 100f;
        var lines = SkillTextFormatter.wrapComponent(font, line, Math.max(1, (int) ((w - 10) / scale)), color);
        int boxH = Math.round(lines.size() * (font.lineHeight + 3) * scale) + 4;
        g.fill(x, y, x + w, y + boxH, bg);
        g.fill(x, y, x + 2, y + boxH, color);
        g.pose().pushMatrix().translate(x + 6, y + 3).scale(scale, scale);
        int py = 0;
        for (var part : lines) {
            g.text(font, part, 0, py, color, false);
            py += font.lineHeight + 3;
        }
        g.pose().popMatrix();
        return y + boxH + 5;
    }
    private void drawPreview(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        var row = selected;
        if (row == null) return;
        var key = row.option();
        boolean audio = key != null && SettingsAudio.CHANNELS.contains(key);
        int tx = x + 10, tw = w - 20;
        boolean showTip = draft.on(KEY_HINTS);
        int tipSpace = showTip ? 20 : 0;
        int limit = y + h - (audio ? 55 : 14) - tipSpace;
        int muted = contrast() ? TEXT : MUTED;
        Astral.icon(g, audio ? "music" : "settings", tx, y + 7, 12);
        PolishDraw.text(g, label(row), tx + 16, y + 9, tw - 20, GOLD);
        int start = y + 25;
        g.enableScissor(tx, start, tx + tw, limit);
        int line = start - detailScroll;
        if (key != null || row.element() != null || row.id().equals("preset") || row.id().equals("hero"))
            line = previewLine(g, value(row), tx, line, tw, TEXT);
        g.fill(tx, line, tx + tw, line + 1, RULE);
        line += 7;
        if (key == HERO_VOLUME || row.group() == HEROES || !row.hero().isEmpty()) {
            var portrait = row.hero().isEmpty() ? hero : CharacterType.byId(row.hero());
            if (key == HERO_VOLUME && portrait == null) portrait = CharacterType.TIANXING;
            if (portrait != null) {
                CharacterPortrait.draw(g, portrait, tx, line, 28, 1);
                g.outline(tx, line, 28, 28, GOLD);
                var info = key == HERO_VOLUME ? t("voice", heroName(portrait)) : heroName(portrait);
                line = Math.max(line + 33, previewLine(g, info, tx + 33, line, tw - 33, JADE));
            }
        }
        if (key == MAP_PALETTE || key == MAP_ALLY || key == MAP_ENEMY || row.group() == MAP) {
            int mode = draft.value(MAP_PALETTE);
            for (int i = 0; i < 2; i++) {
                int cx = tx + 9 + i * tw / 2;
                int color = MapPalette.color(mode, i == 0, draft.value(MAP_ALLY), draft.value(MAP_ENEMY));
                g.pose().pushMatrix().translate(cx, line + 6).rotate(i == 0 ? 0 : (float) Math.PI / 4);
                g.outline(-5, -5, 10, 10, color);
                g.pose().popMatrix();
                PolishDraw.text(g, Component.translatable("myriad.map_options.color" + i), cx + 10, line + 2, tw / 2 - 22, color);
            }
            line += 20;
        }
        if (key != null || row.element() != null) {
            line = previewLine(g, t(changed(row) ? "draft" : "current").copy().append("  ").append(value(row)),
                    tx, line, tw, JADE);
            if (key != null && key.max > 4 && key.max <= 150) {
                progress(g, tx, line, tw, 3, (draft.value(key) - key.min) / (double) (key.max - key.min), JADE);
                line += 10;
            }
            if (changed(row)) {
                var saved = key != null ? format(key, prefs.value(key)) : toggle(prefs.state(row.element()).visible());
                line = previewLine(g, t("current").copy().append("  ").append(saved), tx, line, tw, muted);
            }
        }
        line = previewLine(g, Component.translatable(row.hint()), tx, line, tw, muted);
        if (audio) line = previewCallout(g, t("master"), tx, line, tw, GOLD, 0x552A2112);
        if (row.group() == SOCIAL) line = previewCallout(g, t("readonlyMatch"), tx, line, tw, GOLD, 0x552A2112);
        if (row.group() == GRAPHICS || !row.hero().isEmpty()) line = previewCallout(g, t("cost"), tx, line, tw, GOLD, 0x552A2112);
        var reason = restriction(row);
        if (reason != null) line = previewCallout(g, reason, tx, line, tw, DANGER, 0x552E1418);
        g.disableScissor();
        detailLimit = Math.max(0, line + detailScroll - limit);
        detailScroll = Math.min(detailLimit, detailScroll);
        if (detailLimit > 0) {
            com.myriad.client.gui.lobby.LobbyTheme.scrollCue(g, font, tx, tx + tw, limit, detailScroll, detailLimit);
            int thumb = Math.max(10, (limit - start) * (limit - start) / (limit - start + detailLimit));
            int y1 = start + (limit - start - thumb) * detailScroll / detailLimit;
            g.fill(x + w - 6, y1, x + w - 4, y1 + thumb, GOLD);
        }
        if (showTip) {
            int tipY = limit + 4;
            g.fill(tx, tipY, tx + tw, tipY + 1, RULE);
            PolishDraw.text(g, t("tip"), tx, tipY + 5, tw, muted);
        }
    }

    private void drawPage(GuiGraphicsExtractor g) {
        int end = left + total;
        int side = content - left - 5;
        int h = foot - top - 5;
        int titleEnd = (queued ? queue.getX() : search.getX()) - 6;
        if (titleEnd - left > 30) {
            Astral.icon(g, "gem", left, (top - 18) / 2, 18);
            var header = title.copy();
            if (draft.dirty()) header.append(" · ").append(Component.translatable("myriad.ui.pending", draft.changeCount()));
            PolishDraw.text(g, header, left + 22, top / 2 - 4, titleEnd - left - 22, TEXT);
        }
        panel(g, left, top, side, h);
        panel(g, content, top, middle, h);
        if (preview != 0) {
            panel(g, end - preview, top, preview, h);
            drawPreview(g, end - preview, top, preview, h);
        }
        int reserve = (max == 0 ? 0 : 43) + (preview == 0 ? Math.min(68, middle / 3) : 0);
        int available = middle - reserve - 18;
        String pages = max > 0 ? (first + 1) + "–" + Math.min(first + count, rows.size()) + "/" + rows.size() : "";
        int headingRoom = available - (pages.isEmpty() ? 0 : font.width(pages) + 6);
        var heading = searching() ? t("results") : groupLabel(group, headingRoom);
        boolean split = !pages.isEmpty() && font.width(heading) > headingRoom;
        if (split) {
            PolishDraw.text(g, heading, content + 10, top + 6, available, GOLD);
            PolishDraw.text(g, Component.literal(pages), content + 10, top + 17, available, MUTED);
        } else {
            PolishDraw.text(g, heading, content + 10, top + 12, available, GOLD);
            if (!pages.isEmpty()) g.text(font, pages, content + 16 + font.width(heading), top + 12, MUTED, false);
        }
        int segment = Math.round((middle - 16) * (reduceEffects() ? 1 : PolishMotion.TAB.progress(transition)));
        g.fill(content + 8, body - 3, content + 8 + segment, body - 2, RULE);
        if (rows.isEmpty()) wrapped(g, t("noHits"), content + 10, body + 10, middle - 20, h - 55, MUTED);
        titles.forEach((row, button) -> {
            int y = button.getY();
            Component caption = caption(row);
            if (caption != null) PolishDraw.text(g, caption, button.getX() + 5, y - 10, button.getWidth() - 5, GOLD);
            if (changed(row) || draft.pinned(row.id()) != prefs.pinned().contains(row.id()))
                g.text(font, "*", content + 2, y + 2, GOLD, false);
        });
        if (max > 0) {
            int span = count * rowHeight - 2;
            int size = Math.max(8, span * count / rows.size());
            int y = body + first * (span - size) / max;
            g.fill(content + middle - 5, y, content + middle - 4, y + size, JADE);
        }
        int room = total - Math.min(110, (total - 4) / 4) * 4;
        String badge = prefs.protectedFile() ? "readonly" : prefs.failed() ? "failed"
                : MenuMotion.nowMs() - messageTime < 3000 && !status.isEmpty() && !status.equals("saved") ? status
                : draft.dirty() ? "pending" : "";
        if (!badge.isEmpty()) {
            int color = prefs.failed() || badge.equals("muted") || badge.equals("missing") ? DANGER : JADE;
            if (room >= font.width(t(badge)) + 6) PolishDraw.text(g, t(badge), width / 2 - font.width(t(badge)) / 2, foot + 7, room, color);
            else if (!badge.equals("pending") && (!prefs.failed() || MenuMotion.nowMs() - opened < 3500)) {
                int tw = Math.min(total, font.width(t(badge)) + 12);
                int th = font.split(t(badge), tw - 12).size() * (font.lineHeight + 2) + 8;
                int y = foot - th - 3;
                g.nextStratum();
                g.fill((width - tw) / 2, y, (width + tw) / 2, y + th, INK);
                wrapped(g, t(badge), (width - tw) / 2 + 6, y + 4, tw - 12, th - 8, color);
            }
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        if (refreshing) rebuildWidgets();
        art.draw(g, width, height, PageArt.Theme.SETTINGS, reduceEffects());
        if (dialog == null) {
            if (lastMouseX >= 0 && preview > 0 && SettingsAudio.playing() == null && !search.isFocused()
                    && (mx != lastMouseX || my != lastMouseY) && !minecraft.mouseHandler.isLeftPressed()) {
                for (var entry : titles.entrySet()) {
                    if (entry.getValue().isMouseOver(mx, my)) { select(entry.getKey()); break; }
                }
            }
            lastMouseX = mx;
            lastMouseY = my;
            drawPage(g);
        } else drawDialog(g);
        super.extractRenderState(g, mx, my, dt);
    }
}
